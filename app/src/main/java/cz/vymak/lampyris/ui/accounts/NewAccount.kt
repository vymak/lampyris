package cz.vymak.lampyris.ui.accounts

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.AccountType

/**
 * The way from a screen that needs an account to the editor of a new one and back: [open] shows the account editor
 * above the screen, which keeps everything it has (what was typed also over a process death, in its SavedStateHandle), for
 * an account of one of the given types (the first one is chosen at first), and the id of the saved account comes back as
 * [createdId] until [onTaken]. Closing the editor without saving brings nothing back. The navigation provides it
 * (AppNavHost). The user can change the type meanwhile, so the screen has to say when the account does not fit.
 */
@Immutable
class NewAccount(
    val createdId: String? = null,
    val open: (types: List<AccountType>) -> Unit = {},
    val onTaken: () -> Unit = {},
)

/** Hands every account created through [newAccount] to [onCreated] once. */
@Composable
fun NewAccountEffect(newAccount: NewAccount, onCreated: (accountId: String) -> Unit) {
    val currentOnCreated by rememberUpdatedState(onCreated)
    LaunchedEffect(newAccount.createdId) {
        val id = newAccount.createdId ?: return@LaunchedEffect
        newAccount.onTaken()
        currentOnCreated(id)
    }
}

/** "New account", for the empty state of a screen that cannot go on without one. */
@Composable
fun NewAccountButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
        Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.accounts_add))
    }
}
