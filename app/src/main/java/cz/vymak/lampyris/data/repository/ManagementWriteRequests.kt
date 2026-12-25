package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.api.dto.AccountDetailAttributes
import cz.vymak.lampyris.data.api.dto.PiggyBankAttributes
import cz.vymak.lampyris.data.api.dto.RecurrenceAttributes
import cz.vymak.lampyris.data.api.dto.RuleActionWrite
import cz.vymak.lampyris.data.api.dto.RuleGroupWriteRequest
import cz.vymak.lampyris.data.api.dto.RuleTriggerWrite
import cz.vymak.lampyris.data.api.dto.RuleWriteRequest
import cz.vymak.lampyris.data.api.dto.SubscriptionDetailAttributes
import cz.vymak.lampyris.data.api.dto.TagDetailAttributes
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/**
 * Request bodies of the management writes (docs/API_MANAGEMENT_NOTES.md; its "Reviewer corrections" win). Input
 * problems the server would reject, or that would silently lose data, are reported as [FireflyException.Validation]
 * with the API field key BEFORE anything is sent.
 *
 * Draft semantics: a draft is the COMPLETE desired state (null/blank = none), except where the domain KDoc says
 * "null = unchanged" (group titles, currency codes on update). Values the API cannot clear are never sent as null
 * (the key is omitted instead), and PUT bodies never contain `type` or other keys whose explicit null would wipe data.
 */
internal object ManagementWriteRequests {

    /** DB column size of rule trigger and action values (validation allows more, the DB does not). */
    const val MAX_RULE_VALUE_LENGTH = 255

    /** Upper bound the server accepts for amounts (IsValidPositiveAmount). */
    private val MAX_AMOUNT = BigDecimal("10019092020")

    // -------------------------------------------------------------------------------------------------- Accounts

    /** POST accounts. Only asset, expense, revenue and liability (loan/debt/mortgage) accounts can be created. */
    fun createAccount(draft: AccountDraft): JsonObject {
        val apiType = when (draft.type) {
            AccountType.ASSET -> "asset"
            AccountType.EXPENSE -> "expense"
            AccountType.REVENUE -> "revenue"
            AccountType.LIABILITY -> "liabilities"
            else -> throw validation("type", AppTexts.string(R.string.data_account_type_not_creatable))
        }
        val name = requireText(draft.name, "name", maxLength = 1024)
        return buildJsonObject {
            put("name", name)
            put("type", apiType)
            put("active", draft.active)
            put("include_net_worth", draft.includeInNetWorth)
            draft.iban.text()?.let { put("iban", compactIban(it)) }
            draft.bic.text()?.let { put("bic", it) }
            draft.accountNumber.text()?.let { put("account_number", it) }
            draft.notes.text()?.let { put("notes", it) }
            draft.groupTitle.text()?.let { put("object_group_title", requireLength(it, "object_group_title", 255)) }
            when (draft.type) {
                AccountType.ASSET -> {
                    val role = draft.role ?: throw validation("account_role", AppTexts.string(R.string.data_account_role_required))
                    put("account_role", role.apiValue)
                    if (role == AccountRole.CREDIT_CARD) putCreditCard(draft)
                    draft.currencyCode.text()?.let { put("currency_code", it) }
                    putOpeningBalance(draft, liabilityDirection = null)
                    draft.virtualBalance?.takeIf { it.signum() != 0 }?.let { put("virtual_balance", positiveVirtualBalance(it)) }
                }
                AccountType.LIABILITY -> {
                    val type = draft.liabilityType ?: throw validation("liability_type", AppTexts.string(R.string.data_liability_type_required))
                    val direction = draft.liabilityDirection
                        ?: throw validation("liability_direction", AppTexts.string(R.string.data_liability_direction_required))
                    put("liability_type", type.apiValue)
                    put("liability_direction", direction.apiValue)
                    draft.currencyCode.text()?.let { put("currency_code", it) }
                    putOpeningBalance(draft, liabilityDirection = direction)
                    draft.interest?.let { put("interest", interest(it)) }
                    draft.interestPeriod?.let { put("interest_period", it.apiValue) }
                }
                else -> Unit
            }
        }
    }

    /**
     * PUT accounts/{id}, built against the [current] stored account so that only real changes of optional values
     * are sent: an unchanged opening balance is not rewritten, a cleared one is deleted (`opening_balance: null`), a
     * cleared virtual balance is reset (`null`), an unchanged one is left out (the API refuses a negative one, which
     * the server's web form can store), cleared IBAN/BIC/number/notes are removed, the role (with the credit
     * card fields), the net worth flag and whether it is active only when they change. Never sends `type` (the family
     * comes from [current], [AccountDraft.type] is ignored), `order`, location or `object_group_id`.
     * For liabilities `liability_direction` is always sent, because the server needs it next to an opening balance.
     */
    fun updateAccount(draft: AccountDraft, current: AccountDetailAttributes): JsonObject {
        val family = accountTypeOf(current.type)
        val isAsset = family == AccountType.ASSET
        val isLiability = family == AccountType.LIABILITY
        val name = requireText(draft.name, "name", maxLength = 1024)
        return buildJsonObject {
            put("name", name)
            // An old form must not bring back an account archived elsewhere meanwhile.
            if (draft.active != (draft.storedActive ?: current.active ?: true)) put("active", draft.active)
            // Never echoed: `false` in [current] also stands for no value at all, and such an account counts. Sent back,
            // the server would leave it out from then on.
            val counted = draft.storedInNetWorth ?: current.includeNetWorth ?: true
            if (draft.includeInNetWorth != counted) put("include_net_worth", draft.includeInNetWorth)
            putIfChanged("iban", draft.iban.text()?.let(::compactIban), current.iban.text()?.let(::compactIban), ignoreCase = true)
            putIfChanged("bic", draft.bic.text(), current.bic.text(), ignoreCase = true)
            putIfChanged("account_number", draft.accountNumber.text(), current.accountNumber.text())
            if (draft.notes.text() != current.notes.text()) put("notes", draft.notes.text().orEmpty())
            draft.groupTitle?.let { wanted ->
                val title = wanted.trim()
                val stored = current.objectGroupTitle.text().orEmpty()
                if (title != stored) put("object_group_title", requireLength(title, "object_group_title", 255))
            }
            if (isAsset || isLiability) {
                draft.currencyCode.text()?.let { code ->
                    if (!code.equals(current.currencyCode.text(), ignoreCase = true)) put("currency_code", code)
                }
            }
            if (isAsset) {
                val storedRole = AccountRole.fromApi(current.accountRole)
                val role = draft.role
                if (role != null && role != storedRole) {
                    // A new role ccAsset needs the card fields in the same body.
                    put("account_role", role.apiValue)
                    if (role == AccountRole.CREDIT_CARD) putCreditCard(draft)
                } else if (role == AccountRole.CREDIT_CARD) {
                    val stored = parseLocalDate(current.monthlyPaymentDate)
                    draft.monthlyPaymentDate?.takeIf { it != stored }?.let { put("monthly_payment_date", it.toApi()) }
                }
                putOpeningBalanceUpdate(draft, current, direction = null)
                val wanted = draft.virtualBalance?.takeIf { it.signum() != 0 }
                val stored = current.virtualBalance.toDecimalOrNull()?.takeIf { it.signum() != 0 }
                if (!sameAmount(wanted, stored)) {
                    // null resets it to 0 ("0" itself is rejected by the server).
                    put("virtual_balance", wanted?.let { JsonPrimitive(positiveVirtualBalance(it)) } ?: JsonNull)
                }
            }
            if (isLiability) {
                val direction = draft.liabilityDirection ?: LiabilityDirection.fromApi(current.liabilityDirection)
                    ?: throw validation("liability_direction", AppTexts.string(R.string.data_liability_direction_required))
                draft.liabilityType?.let { put("liability_type", it.apiValue) }
                put("liability_direction", direction.apiValue)
                putOpeningBalanceUpdate(draft, current, direction)
                // interest and interest_period cannot be null on PUT: a missing value keeps the stored one.
                draft.interest?.let { put("interest", interest(it)) }
                draft.interestPeriod?.let { put("interest_period", it.apiValue) }
            }
        }
    }

    /**
     * PUT accounts/{id} that follows a change of the currency or a new opening balance: the opening balance of [draft] once
     * more, or null when there is none. In the request that changes the currency the server still books it in the old one
     * (it reads the currency before it stores the new one), and a new one gets the currency of the server's hidden "Initial
     * balance" account, which stays as it was when the account changed. Only an update of a stored opening balance takes the
     * currency of the account, and an account shows only amounts in its own currency. A date that has not changed goes
     * back as [current] has it, because the server adds the time of day to a day alone.
     */
    fun openingBalanceAgain(draft: AccountDraft, current: AccountDetailAttributes): JsonObject? {
        val family = accountTypeOf(current.type)
        val isLiability = family == AccountType.LIABILITY
        val amount = draft.openingBalance?.takeIf { it.signum() != 0 }
        val date = draft.openingBalanceDate
        if ((family != AccountType.ASSET && !isLiability) || amount == null || date == null) return null
        return buildJsonObject {
            if (isLiability) put("liability_direction", (draft.liabilityDirection?.apiValue ?: current.liabilityDirection))
            put("opening_balance", plain(amount, "opening_balance"))
            put("opening_balance_date", current.openingBalanceDate?.takeIf { parseLocalDate(it) == date } ?: date.toApi())
        }
    }

    private fun JsonObjectBuilder.putCreditCard(draft: AccountDraft) {
        val paymentDate = draft.monthlyPaymentDate
            ?: throw validation("monthly_payment_date", AppTexts.string(R.string.data_credit_card_payment_date_required))
        put("credit_card_type", "monthlyFull")
        put("monthly_payment_date", paymentDate.toApi())
    }

    /** POST: asset amounts keep their sign; liability amounts must be positive ([liabilityDirection] gives the sign). */
    private fun JsonObjectBuilder.putOpeningBalance(draft: AccountDraft, liabilityDirection: LiabilityDirection?) {
        val amount = draft.openingBalance?.takeIf { it.signum() != 0 } ?: return
        if (liabilityDirection != null && amount.signum() < 0) {
            throw validation("opening_balance", AppTexts.string(R.string.data_opening_balance_positive))
        }
        val date = draft.openingBalanceDate
            ?: throw validation("opening_balance_date", AppTexts.string(R.string.data_opening_balance_date_required))
        put("opening_balance", plain(amount, "opening_balance"))
        put("opening_balance_date", date.toApi())
    }

    /**
     * PUT: sends the opening balance only when it (or, for liabilities, the direction that signs it) changed.
     * "0"/null removes it with `opening_balance: null` (a "0" would be ignored by the server).
     */
    private fun JsonObjectBuilder.putOpeningBalanceUpdate(
        draft: AccountDraft,
        current: AccountDetailAttributes,
        direction: LiabilityDirection?,
    ) {
        val isLiability = direction != null
        val wanted = draft.openingBalance?.takeIf { it.signum() != 0 }
        val stored = current.openingBalanceAmount()?.let { if (isLiability) it.abs() else it }
        val storedDate = if (stored != null) parseLocalDate(current.openingBalanceDate) else null
        val directionChanged = direction != null && direction.apiValue != current.liabilityDirection.text()?.lowercase(Locale.ROOT)
        val changed = !sameAmount(wanted, stored) || (wanted != null && draft.openingBalanceDate != storedDate)
        if (!changed && !(directionChanged && wanted != null)) return
        if (wanted == null) {
            if (stored != null) put("opening_balance", JsonNull)
            return
        }
        if (isLiability && wanted.signum() < 0) {
            throw validation("opening_balance", AppTexts.string(R.string.data_opening_balance_positive))
        }
        val date = draft.openingBalanceDate
            ?: throw validation("opening_balance_date", AppTexts.string(R.string.data_opening_balance_date_required))
        put("opening_balance", plain(wanted, "opening_balance"))
        put("opening_balance_date", date.toApi())
    }

    private fun positiveVirtualBalance(amount: BigDecimal): String {
        if (amount.signum() < 0) throw validation("virtual_balance", AppTexts.string(R.string.data_virtual_balance_positive))
        return plain(amount, "virtual_balance")
    }

    private fun interest(value: BigDecimal): String {
        if (value.signum() < 0 || value > BigDecimal(100)) {
            throw validation("interest", AppTexts.string(R.string.data_interest_range, 0, 100))
        }
        return value.withoutTrailingZeros().toPlainString()
    }

    // ---------------------------------------------------------------------------------------------- Categories

    /** POST categories (never `object_group_id`; a new title creates the group). */
    fun createCategory(draft: CategoryDraft): JsonObject = buildJsonObject {
        put("name", requireText(draft.name, "name", maxLength = 100))
        draft.notes.text()?.let { put("notes", it) }
        draft.groupTitle.text()?.let { put("object_group_title", requireLength(it, "object_group_title", 255)) }
    }

    /** PUT categories/{id}: blank notes clear them; group title "" detaches, null keeps the group. */
    fun updateCategory(draft: CategoryDraft): JsonObject = buildJsonObject {
        put("name", requireText(draft.name, "name", maxLength = 100))
        put("notes", draft.notes.text().orEmpty())
        draft.groupTitle?.let { put("object_group_title", requireLength(it.trim(), "object_group_title", 255)) }
    }

    /** Detaches an account, category or subscription from its object group (PUT with only this key). */
    fun detachFromGroupById(): JsonObject = buildJsonObject { put("object_group_id", 0) }

    /** Detaches a piggy bank (`object_group_id: 0` does nothing for piggy banks; an empty title detaches). */
    fun detachPiggyBankFromGroup(): JsonObject = buildJsonObject { put("object_group_title", "") }

    // ---------------------------------------------------------------------------------------------------- Tags

    fun createTag(draft: TagDraft): JsonObject = buildJsonObject {
        put("tag", requireText(draft.name, "tag", maxLength = 1024))
        draft.date?.let { put("date", it.toApi()) }
        draft.description.text()?.let { put("description", it) }
    }

    /**
     * PUT tags/{tag}. The stored location of [current] is sent back unchanged (a PUT without it deletes it); when
     * the tag has no location the three keys are omitted. Blank description and null date clear them.
     */
    fun updateTag(draft: TagDraft, current: TagDetailAttributes): JsonObject = buildJsonObject {
        put("tag", requireText(draft.name, "tag", maxLength = 1024))
        put("date", draft.date?.let { JsonPrimitive(it.toApi()) } ?: JsonNull)
        put("description", draft.description.text().orEmpty())
        val latitude = current.latitude.valueOrNull()
        val longitude = current.longitude.valueOrNull()
        if (latitude != null && longitude != null) {
            put("latitude", latitude)
            put("longitude", longitude)
            put("zoom_level", current.zoomLevel.valueOrNull() ?: JsonPrimitive(DEFAULT_ZOOM_LEVEL))
        }
    }

    private const val DEFAULT_ZOOM_LEVEL = 6

    private fun JsonElement?.valueOrNull(): JsonElement? = this?.takeIf { it !is JsonNull }

    // ------------------------------------------------------------------------------------------------- Budgets

    /** POST budgets. Without an auto-budget no auto_budget_* key is sent ("none" would need an amount). */
    fun createBudget(draft: BudgetDraft): JsonObject = buildJsonObject {
        put("name", requireText(draft.name, "name", maxLength = 100))
        put("active", draft.active)
        draft.notes.text()?.let { put("notes", it) }
        if (draft.autoBudgetType != AutoBudgetType.NONE) putAutoBudget(draft)
    }

    /**
     * PUT budgets/{id}. auto_budget_type is ALWAYS sent with amount and period (the server ignores auto-budget
     * changes without the type); NONE removes an auto-budget and needs a dummy positive amount ("1").
     */
    fun updateBudget(draft: BudgetDraft): JsonObject = buildJsonObject {
        put("name", requireText(draft.name, "name", maxLength = 100))
        put("active", draft.active)
        put("notes", draft.notes.text().orEmpty())
        if (draft.autoBudgetType == AutoBudgetType.NONE) {
            put("auto_budget_type", AutoBudgetType.NONE.apiValue)
            put("auto_budget_amount", "1")
            put("auto_budget_period", draft.autoBudgetPeriod.apiValue)
        } else {
            putAutoBudget(draft)
        }
    }

    private fun JsonObjectBuilder.putAutoBudget(draft: BudgetDraft) {
        val amount = draft.autoBudgetAmount?.takeIf { it.signum() > 0 }
            ?: throw validation("auto_budget_amount", AppTexts.string(R.string.data_auto_budget_amount_required))
        put("auto_budget_type", draft.autoBudgetType.apiValue)
        put("auto_budget_amount", plain(amount, "auto_budget_amount"))
        put("auto_budget_period", draft.autoBudgetPeriod.apiValue)
        draft.autoBudgetCurrencyCode.text()?.let { put("auto_budget_currency_code", it) }
    }

    /** Checks the input of setBudgetLimit; returns the amount to store, or null to delete the limit. */
    fun budgetLimitAmount(start: LocalDate, end: LocalDate, amount: BigDecimal?): String? {
        if (!start.isBefore(end)) {
            throw validation("start", AppTexts.string(R.string.data_period_start_before_end))
        }
        val positive = amount?.takeIf { it.signum() > 0 } ?: return null
        return plain(positive, "amount")
    }

    // ------------------------------------------------------------------------------------------- Subscriptions

    /** POST subscriptions; `active` is always sent (the server default is inactive). */
    fun createSubscription(draft: SubscriptionDraft): JsonObject {
        checkSubscription(draft)
        return buildJsonObject {
            putSubscriptionFields(draft)
            draft.notes.text()?.let { put("notes", it) }
            draft.endDate?.let { put("end_date", it.toApi()) }
            draft.extensionDate?.let { put("extension_date", it.toApi()) }
            draft.groupTitle.text()?.let { put("object_group_title", requireLength(it, "object_group_title", 255)) }
        }
    }

    /**
     * PUT subscriptions/{id} WITHOUT the object group (see [subscriptionGroupUpdate]: a group change in the same PUT
     * would skip the rename of rules). end_date and extension_date cannot be removed through the API, so clearing a
     * stored one is rejected here instead of being silently ignored. repeat_freq is always sent: for a stored
     * frequency the API cannot write (daily) the editor makes the user choose one, and every choice (weekly too)
     * must be stored.
     */
    fun updateSubscription(draft: SubscriptionDraft, current: SubscriptionDetailAttributes): JsonObject {
        checkSubscription(draft)
        if (draft.endDate == null && parseLocalDate(current.endDate) != null) {
            throw validation("end_date", AppTexts.string(R.string.data_subscription_end_date_not_removable))
        }
        if (draft.extensionDate == null && parseLocalDate(current.extensionDate) != null) {
            throw validation("extension_date", AppTexts.string(R.string.data_subscription_extension_date_not_removable))
        }
        return buildJsonObject {
            putSubscriptionFields(draft, storedCurrencyCode = current.currencyCode)
            put("notes", draft.notes.text().orEmpty())
            draft.endDate?.let { put("end_date", it.toApi()) }
            draft.extensionDate?.let { put("extension_date", it.toApi()) }
        }
    }

    /**
     * Second PUT for the subscription's object group, or null when [storedTitle] (from the response of the first
     * PUT) already matches. "" detaches.
     */
    fun subscriptionGroupUpdate(draft: SubscriptionDraft, storedTitle: String?): JsonObject? {
        val wanted = draft.groupTitle?.trim() ?: return null
        if (wanted == storedTitle.text().orEmpty()) return null
        return buildJsonObject { put("object_group_title", requireLength(wanted, "object_group_title", 255)) }
    }

    private fun checkSubscription(draft: SubscriptionDraft) {
        requireText(draft.name, "name", maxLength = 255)
        if (draft.amountMin.signum() <= 0) throw validation("amount_min", AppTexts.string(R.string.data_amount_positive))
        if (draft.amountMax.signum() <= 0) throw validation("amount_max", AppTexts.string(R.string.data_amount_positive))
        if (draft.amountMin > draft.amountMax) {
            throw validation("amount_min", AppTexts.string(R.string.data_subscription_amount_min_above_max))
        }
        if (draft.skip !in 0..31) throw validation("skip", AppTexts.string(R.string.data_skip_range))
        draft.endDate?.let {
            if (!it.isAfter(draft.date)) throw validation("end_date", AppTexts.string(R.string.data_subscription_end_date_after_first))
        }
        draft.extensionDate?.let {
            if (!it.isAfter(draft.date)) throw validation("extension_date", AppTexts.string(R.string.data_subscription_extension_date_after_first))
        }
    }

    /** The currency is sent only when it differs from [storedCurrencyCode] (create: whenever it is set). */
    private fun JsonObjectBuilder.putSubscriptionFields(
        draft: SubscriptionDraft,
        storedCurrencyCode: String? = null,
    ) {
        put("name", draft.name.trim())
        put("amount_min", plain(draft.amountMin, "amount_min"))
        put("amount_max", plain(draft.amountMax, "amount_max"))
        put("date", draft.date.toApi())
        put("repeat_freq", draft.repeatFrequency.apiValue)
        put("skip", draft.skip)
        put("active", draft.active)
        draft.currencyCode.text()?.let { code ->
            if (!code.equals(storedCurrencyCode.text(), ignoreCase = true)) put("currency_code", code)
        }
    }

    // --------------------------------------------------------------------------------------------- Piggy banks

    /**
     * POST piggy-banks. Every account starts with "0" saved (a higher amount than is free on the account would make
     * the server silently skip the account); "0" target = no target. [currencyId] is the piggy bank currency id
     * (the server would fall back to the primary currency with a code only).
     */
    fun createPiggyBank(draft: PiggyBankDraft, currencyId: String, today: LocalDate): JsonObject {
        val name = requireText(draft.name, "name", maxLength = 255)
        val accounts = checkPiggyAccounts(draft)
        val start = draft.startDate ?: today
        checkPiggyDates(start, draft.targetDate)
        return buildJsonObject {
            put("name", name)
            putJsonArray("accounts") {
                accounts.forEach { id ->
                    addJsonObject {
                        put("account_id", idElement(id))
                        put("current_amount", "0")
                    }
                }
            }
            put("target_amount", piggyTarget(draft.targetAmount))
            put("start_date", start.toApi())
            draft.targetDate?.let { put("target_date", it.toApi()) }
            put("transaction_currency_id", idElement(currencyId))
            draft.notes.text()?.let { put("notes", it) }
            draft.groupTitle.text()?.let { put("object_group_title", requireLength(it, "object_group_title", 255)) }
        }
    }

    /**
     * PUT piggy-banks/{id}. The `accounts` list REPLACES the linked set, so it lists every account of the draft:
     * already linked ones with their CURRENT saved amount exactly as read from [current], new ones with "0".
     * Unlinking an account that holds money, or a target below the saved total, is rejected here unless the user
     * confirmed it ([PiggyBankDraft.moneyRemovalConfirmed]): the server drops the share of an unlinked account, then
     * takes what exceeds the target from the linked ones (ModifiesPiggyBanks::update), without a word about either.
     * start_date is never null (null would clear it); without one here and on the server it is left out.
     */
    fun updatePiggyBank(draft: PiggyBankDraft, current: PiggyBankAttributes): JsonObject {
        val name = requireText(draft.name, "name", maxLength = 255)
        val accounts = checkPiggyAccounts(draft)
        val stored = current.accounts.mapNotNull { account ->
            account.accountId.text()?.let { it to (account.currentAmount.text() ?: "0") }
        }.toMap()
        if (!draft.moneyRemovalConfirmed) checkNoMoneyRemoved(draft, accounts, stored, current)
        val start = draft.startDate ?: parseLocalDate(current.startDate)
        if (start != null) checkPiggyDates(start, draft.targetDate)
        return buildJsonObject {
            put("name", name)
            put("target_amount", piggyTarget(draft.targetAmount))
            start?.let { put("start_date", it.toApi()) }
            put("target_date", draft.targetDate?.let { JsonPrimitive(it.toApi()) } ?: JsonNull)
            put("notes", draft.notes.text().orEmpty())
            putJsonArray("accounts") {
                accounts.forEach { id ->
                    addJsonObject {
                        put("account_id", idElement(id))
                        put("current_amount", stored[id] ?: "0")
                    }
                }
            }
            draft.currencyId.text()?.let { wanted ->
                if (wanted != current.currencyId.text()) put("transaction_currency_id", idElement(wanted))
            }
            draft.groupTitle?.let { wanted ->
                val title = wanted.trim()
                if (title != current.objectGroupTitle.text().orEmpty()) {
                    put("object_group_title", requireLength(title, "object_group_title", 255))
                }
            }
        }
    }

    /** Refuses an update after which the piggy bank would hold less money ([stored] = saved amount by account id). */
    private fun checkNoMoneyRemoved(
        draft: PiggyBankDraft,
        accounts: List<String>,
        stored: Map<String, String>,
        current: PiggyBankAttributes,
    ) {
        stored.forEach { (accountId, amount) ->
            if (accountId !in accounts && (amount.toDecimalOrNull()?.signum() ?: 0) > 0) {
                val accountName = current.accounts.firstOrNull { it.accountId.text() == accountId }?.name.text() ?: accountId
                val saved = amount.toDecimalOrNull()?.withoutTrailingZeros()?.toPlainString() ?: amount
                throw validation(
                    "accounts",
                    AppTexts.string(R.string.data_piggy_account_holds_money, accountName, saved),
                )
            }
        }
        val savedTotal = stored.filterKeys { it in accounts }.values
            .fold(BigDecimal.ZERO) { acc, amount -> acc + (amount.toDecimalOrNull() ?: BigDecimal.ZERO) }
        val target = draft.targetAmount?.takeIf { it.signum() > 0 }
        if (target != null && savedTotal > target) {
            throw validation(
                "target_amount",
                AppTexts.string(R.string.data_piggy_target_below_saved, savedTotal.withoutTrailingZeros().toPlainString()),
            )
        }
    }

    private fun checkPiggyAccounts(draft: PiggyBankDraft): List<String> {
        val accounts = draft.accountIds.mapNotNull { it.text() }.distinct()
        if (accounts.isEmpty()) throw validation("accounts", AppTexts.string(R.string.data_piggy_account_required))
        return accounts
    }

    private fun checkPiggyDates(start: LocalDate, target: LocalDate?) {
        if (target != null && !target.isAfter(start)) {
            throw validation("target_date", AppTexts.string(R.string.data_piggy_target_date_after_start))
        }
    }

    private fun piggyTarget(target: BigDecimal?): String {
        val value = target?.takeIf { it.signum() != 0 } ?: return "0"
        if (value.signum() < 0) throw validation("target_amount", AppTexts.string(R.string.data_piggy_target_negative))
        return plain(value, "target_amount")
    }

    // --------------------------------------------------------------------------------------------------- Rules

    /** POST rule-groups (description omitted when blank). */
    fun createRuleGroup(draft: RuleGroupDraft): RuleGroupWriteRequest = RuleGroupWriteRequest(
        title = requireText(draft.title, "title", maxLength = 100),
        description = draft.description.text(),
        active = draft.active,
    )

    /** PUT rule-groups/{id}: never null (null order would move the group to the top); "" clears the description. */
    fun updateRuleGroup(draft: RuleGroupDraft): RuleGroupWriteRequest = RuleGroupWriteRequest(
        title = requireText(draft.title, "title", maxLength = 100),
        description = draft.description.text().orEmpty(),
        active = draft.active,
    )

    /**
     * POST/PUT rules: the complete rule with EVERY trigger and action item (type, value, prohibited, active,
     * stop_processing, order), `strict` explicit, no nulls. Needs at least one active trigger with a value and one
     * active action; values are limited to [MAX_RULE_VALUE_LENGTH] characters (rejected, never truncated). The
     * description is the plain text the user typed (the server escapes it again on save).
     */
    fun rule(draft: RuleDraft): RuleWriteRequest {
        val title = requireText(draft.title, "title", maxLength = 100)
        val groupId = draft.groupId.text() ?: throw validation("rule_group_id", AppTexts.string(R.string.data_rule_group_required))
        val triggers = draft.triggers.filter { it.type.isNotBlank() && it.type.trim() != USER_ACTION_TRIGGER }
        if (triggers.isEmpty()) throw validation("triggers", AppTexts.string(R.string.data_rule_trigger_required))
        if (triggers.none { it.active }) throw validation("triggers", AppTexts.string(R.string.data_rule_trigger_active_required))
        if (draft.actions.none { it.type.isNotBlank() }) throw validation("actions", AppTexts.string(R.string.data_rule_action_required))
        val actions = draft.actions.filter { it.type.isNotBlank() }
        if (actions.none { it.active }) throw validation("actions", AppTexts.string(R.string.data_rule_action_active_required))
        return RuleWriteRequest(
            title = title,
            description = draft.description.text().orEmpty(),
            ruleGroupId = groupId,
            trigger = draft.moment.apiValue,
            active = draft.active,
            strict = draft.strict,
            stopProcessing = draft.stopProcessing,
            triggers = triggers.mapIndexed { index, trigger ->
                val field = "triggers.$index.value"
                val type = trigger.type.trim().removePrefix("-")
                // Triggers without a value need exactly "true"; every other trigger needs a non-empty value (the
                // server does not check that, and an empty "contains" would match everything).
                val value = if (type in NO_VALUE_TRIGGERS) "true" else trigger.value.trim()
                if (value.isEmpty()) throw validation(field, AppTexts.string(R.string.data_rule_trigger_value_required))
                RuleTriggerWrite(
                    type = type,
                    value = ruleValue(value, field),
                    prohibited = trigger.prohibited || trigger.type.trim().startsWith("-"),
                    active = trigger.active,
                    stopProcessing = trigger.stopProcessing,
                    order = index + 1,
                )
            },
            actions = actions.mapIndexed { index, action ->
                RuleActionWrite(
                    type = action.type.trim(),
                    value = ruleValue(action.value.trim(), "actions.$index.value"),
                    active = action.active,
                    stopProcessing = action.stopProcessing,
                    order = index + 1,
                )
            },
        )
    }

    /** The 22 canonical trigger keys without a value (v6.7.15); their value is always "true". */
    val NO_VALUE_TRIGGERS: Set<String> = setOf(
        "reconciled", "has_attachments", "has_no_attachments", "has_any_category", "has_no_category",
        "has_any_budget", "has_no_budget", "has_any_bill", "has_no_bill", "has_any_tag", "has_no_tag",
        "any_notes", "no_notes", "any_external_url", "no_external_url", "any_external_id", "no_external_id",
        "source_is_cash", "destination_is_cash", "account_is_cash", "has_foreign_amount", "exists",
    )

    private fun ruleValue(value: String, field: String): String {
        if (value.length > MAX_RULE_VALUE_LENGTH) {
            throw validation(field, AppTexts.string(R.string.data_rule_value_too_long, MAX_RULE_VALUE_LENGTH))
        }
        return value
    }

    // --------------------------------------------------------------------------------------------- Recurrences

    /**
     * POST recurrences: one repetition and one transaction. End condition: forever = explicit `repeat_until: null`,
     * until a date = `repeat_until`, N times = only `nr_of_repetitions` (the repeat_until key left out). Empty
     * description, notes and tags are omitted (they would give 422). Accounts, category, budget and subscription
     * (`bill_id`) are sent as ids.
     */
    fun createRecurrence(draft: RecurrenceDraft): JsonObject {
        val type = recurrenceType(draft.type)
        checkRecurrence(draft)
        return buildJsonObject {
            put("type", type)
            put("title", draft.title.trim())
            draft.description.text()?.let { put("description", it) }
            put("first_date", draft.firstDate.toApi())
            putEndCondition(draft)
            put("apply_rules", draft.applyRules)
            put("active", draft.active)
            draft.notes.text()?.let { put("notes", it) }
            putRepetitions(draft)
            putJsonArray("transactions") {
                addJsonObject { putRecurrenceTransaction(draft, transactionId = null, update = false) }
            }
        }
    }

    /**
     * PUT recurrences/{id} for a recurrence with exactly one repetition and one transaction ([current]): never sends
     * `type` (it cannot change), always sends `transactions: [{id, ...}]` with the stored transaction id and the full
     * repetition `{type, moment, skip, weekend}`. The description cannot be cleared (omitted when blank). Notes are
     * sent only when they changed: the server removes line breaks from notes on PUT, so re-sending unchanged
     * multi-line notes (e.g. when only the amount changes) would flatten them.
     */
    fun updateRecurrence(draft: RecurrenceDraft, current: RecurrenceAttributes): JsonObject {
        if (current.repetitions.size != 1 || current.transactions.size != 1) {
            throw validation(
                "repetitions",
                AppTexts.string(R.string.data_recurrence_web_only),
            )
        }
        val storedType = TransactionType.fromApi(current.type)
        if (storedType != draft.type) {
            throw validation("type", AppTexts.string(R.string.data_recurrence_type_not_changeable))
        }
        val storedTransactionId = current.transactions.single().id.text()
            ?: throw FireflyException.Server(0, "The recurrence transaction has no id")
        val draftTransactionId = draft.transactionId.text()
        if (draftTransactionId != null && draftTransactionId != storedTransactionId) {
            throw validation("transactions.0.id", AppTexts.string(R.string.data_recurrence_changed))
        }
        checkRecurrence(draft)
        return buildJsonObject {
            put("title", draft.title.trim())
            draft.description.text()?.let { put("description", it) }
            put("first_date", draft.firstDate.toApi())
            putEndCondition(draft)
            put("apply_rules", draft.applyRules)
            put("active", draft.active)
            if (draft.notes.normalizedNotes() != current.notes.normalizedNotes()) put("notes", draft.notes.text().orEmpty())
            putRepetitions(draft)
            putJsonArray("transactions") {
                addJsonObject { putRecurrenceTransaction(draft, storedTransactionId, update = true) }
            }
        }
    }

    /**
     * PUT recurrences/{id} that only pauses or resumes. `transactions` is required on every PUT; it lists every stored
     * transaction by id only (an unlisted one would be deleted, an id-only item stays unchanged), and without
     * `repetitions` and `notes` nothing else is touched (notes keep their line breaks).
     */
    fun recurrenceActive(active: Boolean, current: RecurrenceAttributes): JsonObject {
        val ids = current.transactions.map { it.id.text() ?: throw FireflyException.Server(0, "The recurrence transaction has no id") }
        if (ids.isEmpty()) throw FireflyException.Server(0, "The recurrence has no transaction")
        return buildJsonObject {
            put("active", active)
            putJsonArray("transactions") { ids.forEach { id -> addJsonObject { put("id", id) } } }
        }
    }

    /** Notes as compared for "changed": trimmed, line endings unified, null when empty. */
    private fun String?.normalizedNotes(): String? = text()?.replace("\r\n", "\n")?.replace('\r', '\n')

    private fun recurrenceType(type: TransactionType): String = when (type) {
        TransactionType.WITHDRAWAL -> "withdrawal"
        TransactionType.DEPOSIT -> "deposit"
        TransactionType.TRANSFER -> "transfer"
        else -> throw validation("type", AppTexts.string(R.string.data_recurrence_type_invalid))
    }

    private fun checkRecurrence(draft: RecurrenceDraft) {
        requireText(draft.title, "title", maxLength = 255)
        if (draft.repeatUntil != null && draft.nrOfRepetitions != null) {
            throw validation("repeat_until", AppTexts.string(R.string.data_recurrence_end_both))
        }
        draft.nrOfRepetitions?.let {
            if (it !in 1..255) throw validation("nr_of_repetitions", AppTexts.string(R.string.data_recurrence_repetitions_range))
        }
        draft.repeatUntil?.let {
            if (it.isBefore(draft.firstDate)) throw validation("repeat_until", AppTexts.string(R.string.data_recurrence_end_after_first))
        }
        if (draft.repetitionSkip !in 0..31) throw validation("repetitions.0.skip", AppTexts.string(R.string.data_skip_range))
        if (draft.amount.signum() <= 0) throw validation("transactions.0.amount", AppTexts.string(R.string.data_amount_positive))
        requireText(
            draft.transactionDescription,
            "transactions.0.description",
            maxLength = 255,
            emptyMessage = AppTexts.string(R.string.data_description_required),
        )
        if (draft.sourceId.text() == null) throw validation("transactions.0.source_id", AppTexts.string(R.string.data_source_account_required))
        if (draft.destinationId.text() == null) {
            throw validation("transactions.0.destination_id", AppTexts.string(R.string.data_destination_account_required))
        }
    }

    /**
     * Same keys on POST and PUT. N times: only nr_of_repetitions (an explicit repeat_until null would count as "now"
     * on create; on PUT a non-zero count clears repeat_until). Until a date: repeat_until (on PUT it also resets the
     * count). Forever: an explicit `repeat_until: null` (on PUT it also resets the count).
     */
    private fun JsonObjectBuilder.putEndCondition(draft: RecurrenceDraft) {
        val count = draft.nrOfRepetitions
        val until = draft.repeatUntil
        when {
            count != null -> put("nr_of_repetitions", count)
            until != null -> put("repeat_until", until.toApi())
            else -> put("repeat_until", JsonNull)
        }
    }

    private fun JsonObjectBuilder.putRepetitions(draft: RecurrenceDraft) {
        val moment = if (draft.repetitionType == RepetitionType.DAILY) "" else draft.repetitionMoment.trim()
        putJsonArray("repetitions") {
            addJsonObject {
                put("type", draft.repetitionType.apiValue)
                put("moment", moment) // always a JSON string
                put("skip", draft.repetitionSkip)
                put("weekend", draft.weekend.apiValue) // 1..4, never null
            }
        }
    }

    /** Budget and subscription only for withdrawals; on PUT a missing link is sent as null (removes it). */
    private fun JsonObjectBuilder.putRecurrenceTransaction(draft: RecurrenceDraft, transactionId: String?, update: Boolean) {
        transactionId?.let { put("id", it) }
        put("description", draft.transactionDescription.trim())
        put("amount", plain(draft.amount, "transactions.0.amount"))
        draft.currencyCode.text()?.let { put("currency_code", it) }
        put("source_id", idElement(draft.sourceId.trim()))
        put("destination_id", idElement(draft.destinationId.trim()))
        val isWithdrawal = draft.type == TransactionType.WITHDRAWAL
        putLink("category_id", draft.categoryId.text(), update)
        putLink("budget_id", draft.budgetId.text()?.takeIf { isWithdrawal }, update)
        putLink("bill_id", draft.subscriptionId.text()?.takeIf { isWithdrawal }, update)
        val tags = draft.tags.mapNotNull { it.text() }.distinct()
        // Create: [] gives 422, so the key is omitted. Update: [] removes every tag.
        if (tags.isNotEmpty() || update) putJsonArray("tags") { tags.forEach { add(JsonPrimitive(it)) } }
    }

    /** Create: omitted when null. Update: null removes the link ("0" would be rejected for categories). */
    private fun JsonObjectBuilder.putLink(key: String, id: String?, update: Boolean) {
        when {
            id != null -> put(key, idElement(id))
            update -> put(key, JsonNull)
        }
    }

    // ------------------------------------------------------------------------------------------------- Helpers

    /** Numeric ids as JSON numbers (several request fields are integers), anything else as a string. */
    fun idElement(id: String): JsonPrimitive = id.trim().toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(id.trim())

    private fun compactIban(iban: String): String = iban.filterNot { it.isWhitespace() }

    private fun sameAmount(a: BigDecimal?, b: BigDecimal?): Boolean =
        if (a == null || b == null) a == null && b == null else a.compareTo(b) == 0

    private fun JsonObjectBuilder.putIfChanged(key: String, wanted: String?, stored: String?, ignoreCase: Boolean = false) {
        val same = if (wanted == null || stored == null) wanted == stored else wanted.equals(stored, ignoreCase)
        if (!same) put(key, wanted?.let { JsonPrimitive(it) } ?: JsonNull)
    }

    /** Plain decimal string with a dot, never an exponent; amounts beyond the server limit are rejected. */
    private fun plain(amount: BigDecimal, field: String): String {
        if (amount.abs() >= MAX_AMOUNT) throw validation(field, AppTexts.string(R.string.data_amount_too_high))
        return amount.toPlainString()
    }

    private fun requireText(value: String, field: String, maxLength: Int, emptyMessage: String? = null): String {
        val text = value.trim()
        if (text.isEmpty()) throw validation(field, emptyMessage ?: AppTexts.string(R.string.data_name_required))
        return requireLength(text, field, maxLength)
    }

    private fun requireLength(value: String, field: String, maxLength: Int): String {
        if (value.length > maxLength) throw validation(field, AppTexts.string(R.string.data_text_too_long, maxLength))
        return value
    }

    private fun String?.text(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    fun validation(field: String, message: String): FireflyException.Validation =
        FireflyException.Validation(message, mapOf(field to listOf(message)))
}
