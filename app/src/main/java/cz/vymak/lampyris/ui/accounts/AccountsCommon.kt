package cz.vymak.lampyris.ui.accounts

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.ui.components.accountSubtitle

/*
 * Small helpers shared by the accounts list and the account detail.
 */

/** Liability direction: "dlužím" / "dluží mi" ([long]: "Dlužím já" / "Dluží mi někdo"); null when unknown. */
@Composable
internal fun liabilityDirectionLabel(direction: String?, long: Boolean = false): String? =
    when (direction?.lowercase()) {
        // Firefly III: debit = "I owe this debt to somebody else", credit = "I am owed this debt".
        "debit" -> stringResource(if (long) R.string.accounts_direction_debit_long else R.string.accounts_direction_debit_short)
        "credit" -> stringResource(if (long) R.string.accounts_direction_credit_long else R.string.accounts_direction_credit_short)
        else -> null
    }

/**
 * Most specific kind of the account: asset role ("Spořicí účet"), liability type with direction
 * ("Hypotéka · dlužím"), otherwise the account type ("Výdajový účet").
 */
@Composable
internal fun accountKindText(account: Account): String {
    val base = accountSubtitle(account)
    if (account.type != AccountType.LIABILITY) return base
    val direction = liabilityDirectionLabel(account.liabilityDirection) ?: return base
    return "$base · $direction"
}

/**
 * Shape of a row in a segmented (grouped) list: the first and last rows of a group get large outer corners, the
 * rows in between small ones, so the group reads as one rounded card with thin gaps.
 */
internal fun segmentShape(index: Int, count: Int, outer: Dp = 24.dp, inner: Dp = 6.dp): Shape {
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}
