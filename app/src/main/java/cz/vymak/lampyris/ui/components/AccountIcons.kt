package cz.vymak.lampyris.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Balance
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.CreditScore
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Handshake
import androidx.compose.material.icons.rounded.House
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.RequestQuote
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType

/** Icon for an account by its type, asset role and liability type. */
fun accountIcon(account: Account): ImageVector = accountIcon(account.type, account.role, account.liabilityType)

/**
 * Icon by account type: assets by role (bank, savings, shared, credit card, cash wallet), liabilities by type
 * (mortgage, loan, debt), expense accounts a shop, revenue accounts a briefcase.
 */
fun accountIcon(type: AccountType, role: String? = null, liabilityType: String? = null): ImageVector = when (type) {
    AccountType.ASSET -> when (role) {
        "savingAsset" -> Icons.Rounded.Savings
        "sharedAsset" -> Icons.Rounded.Groups
        "ccAsset" -> Icons.Rounded.CreditCard
        "cashWalletAsset" -> Icons.Rounded.AccountBalanceWallet
        else -> Icons.Rounded.AccountBalance
    }
    AccountType.LIABILITY -> when (liabilityType?.lowercase()) {
        "mortgage" -> Icons.Rounded.House
        "loan" -> Icons.Rounded.RequestQuote
        "debt" -> Icons.Rounded.Handshake
        else -> Icons.Rounded.CreditScore
    }
    AccountType.EXPENSE -> Icons.Rounded.Storefront
    AccountType.REVENUE -> Icons.Rounded.Work
    AccountType.CASH -> Icons.Rounded.Payments
    AccountType.INITIAL_BALANCE -> Icons.Rounded.Flag
    AccountType.RECONCILIATION -> Icons.Rounded.Balance
    AccountType.OTHER -> Icons.Rounded.AccountBalance
}

/**
 * Round tonal avatar of an account ([accountIcon] in a circle). Liabilities use the tertiary container, everything
 * else the secondary container, unless colours are given. Decorative by default (the account name is next to it).
 */
@Composable
fun AccountTypeIcon(
    account: Account,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    containerColor: Color = if (account.type == AccountType.LIABILITY) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    },
    contentColor: Color = if (account.type == AccountType.LIABILITY) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    },
    contentDescription: String? = null,
) {
    CircleIcon(
        icon = accountIcon(account),
        contentDescription = contentDescription,
        modifier = modifier,
        size = size,
        containerColor = containerColor,
        contentColor = contentColor,
    )
}
