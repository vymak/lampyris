package cz.vymak.lampyris.ui.components

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType

/** "Výdaj", "Příjem", "Převod", ... */
@StringRes
fun transactionTypeLabelRes(type: TransactionType): Int = when (type) {
    TransactionType.WITHDRAWAL -> R.string.common_type_withdrawal
    TransactionType.DEPOSIT -> R.string.common_type_deposit
    TransactionType.TRANSFER -> R.string.common_type_transfer
    TransactionType.RECONCILIATION -> R.string.common_type_reconciliation
    TransactionType.OPENING_BALANCE -> R.string.common_type_opening_balance
    TransactionType.LIABILITY_CREDIT -> R.string.common_type_liability_credit
    TransactionType.OTHER -> R.string.common_type_other
}

/** Czech name of a transaction type: "Výdaj", "Příjem", "Převod", ... */
@Composable
fun transactionTypeLabel(type: TransactionType): String = stringResource(transactionTypeLabelRes(type))

/** Plural filter label: "Vše", "Výdaje", "Příjmy", "Převody". */
@StringRes
fun transactionListTypeLabelRes(type: TransactionListType): Int = when (type) {
    TransactionListType.ALL -> R.string.common_types_all
    TransactionListType.WITHDRAWAL -> R.string.common_types_withdrawals
    TransactionListType.DEPOSIT -> R.string.common_types_deposits
    TransactionListType.TRANSFER -> R.string.common_types_transfers
}

/** "Účet aktiv", "Výdajový účet", "Příjmový účet", "Závazek", ... */
@StringRes
fun accountTypeLabelRes(type: AccountType): Int = when (type) {
    AccountType.ASSET -> R.string.common_account_type_asset
    AccountType.EXPENSE -> R.string.common_account_type_expense
    AccountType.REVENUE -> R.string.common_account_type_revenue
    AccountType.LIABILITY -> R.string.common_account_type_liability
    AccountType.CASH -> R.string.common_account_type_cash
    AccountType.INITIAL_BALANCE -> R.string.common_account_type_initial_balance
    AccountType.RECONCILIATION -> R.string.common_account_type_reconciliation
    AccountType.OTHER -> R.string.common_account_type_other
}

/** Czech name of an account type. */
@Composable
fun accountTypeLabel(type: AccountType): String = stringResource(accountTypeLabelRes(type))

/** Group title for an account list filter: "Účty", "Výdajové účty", "Příjmové účty", "Závazky", "Vše". */
@StringRes
fun accountListTypeLabelRes(type: AccountListType): Int = when (type) {
    AccountListType.ASSET -> R.string.common_account_group_asset
    AccountListType.EXPENSE -> R.string.common_account_group_expense
    AccountListType.REVENUE -> R.string.common_account_group_revenue
    AccountListType.LIABILITIES -> R.string.common_account_group_liabilities
    AccountListType.ALL -> R.string.common_all
}

/** Asset account role (defaultAsset, savingAsset, sharedAsset, ccAsset, cashWalletAsset) or null when unknown. */
@StringRes
fun accountRoleLabelRes(role: String?): Int? = when (role) {
    "defaultAsset" -> R.string.common_account_role_default
    "savingAsset" -> R.string.common_account_role_saving
    "sharedAsset" -> R.string.common_account_role_shared
    "ccAsset" -> R.string.common_account_role_credit_card
    "cashWalletAsset" -> R.string.common_account_role_cash_wallet
    else -> null
}

/** Czech name of an asset account role ("Běžný účet", "Spořicí účet", ...), or null when unknown. */
@Composable
fun accountRoleLabel(role: String?): String? = accountRoleLabelRes(role)?.let { stringResource(it) }

/** Liability type (loan, debt, mortgage) or null when unknown. */
@StringRes
fun liabilityTypeLabelRes(liabilityType: String?): Int? = when (liabilityType?.lowercase()) {
    "loan" -> R.string.common_liability_loan
    "debt" -> R.string.common_liability_debt
    "mortgage" -> R.string.common_liability_mortgage
    else -> null
}

/** Czech name of a liability type ("Půjčka", "Dluh", "Hypotéka"), or null when unknown. */
@Composable
fun liabilityTypeLabel(liabilityType: String?): String? = liabilityTypeLabelRes(liabilityType)?.let { stringResource(it) }

/**
 * The most specific description of an account for a subtitle: its role for asset accounts ("Spořicí účet"), its
 * liability type for liabilities ("Hypotéka"), otherwise its type ("Výdajový účet").
 */
@Composable
fun accountSubtitle(account: Account): String {
    val res = when (account.type) {
        AccountType.ASSET -> accountRoleLabelRes(account.role)
        AccountType.LIABILITY -> liabilityTypeLabelRes(account.liabilityType)
        else -> null
    } ?: accountTypeLabelRes(account.type)
    return stringResource(res)
}

/**
 * [accountSubtitle], or null when it would only repeat the account's name (an account called "Běžný účet" with the
 * role "Běžný účet").
 */
@Composable
fun accountSubtitleUnlessName(account: Account): String? =
    accountSubtitle(account).takeUnless { it.equals(account.name.trim(), ignoreCase = true) }

/** Subscription repeat frequency (daily, weekly, monthly, quarterly, half-year, yearly) or null when unknown. */
@StringRes
fun repeatFrequencyLabelRes(frequency: String?): Int? = when (frequency?.lowercase()) {
    "daily" -> R.string.common_freq_daily
    "weekly" -> R.string.common_freq_weekly
    "monthly" -> R.string.common_freq_monthly
    "quarterly" -> R.string.common_freq_quarterly
    "half-year", "half_year", "halfyear" -> R.string.common_freq_half_year
    "yearly" -> R.string.common_freq_yearly
    else -> null
}

/** Czech repeat frequency ("Měsíčně", ...); falls back to the raw value. */
@Composable
fun repeatFrequencyLabel(frequency: String): String =
    repeatFrequencyLabelRes(frequency)?.let { stringResource(it) } ?: frequency
