package cz.vymak.lampyris.ui.piggybanks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.ui.common.rememberSaveableOf
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.AmountOperatorKeys
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberAmountFieldState
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.amountExpressionPreview
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.isAmountExpression
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import java.math.BigDecimal

/**
 * Bottom sheet to add money to or withdraw it from [piggyBank]. Shows an account picker when the piggy bank has more
 * than one linked account, validates the amount locally and shows the server's validation message on failure. When
 * [AmountSheetState.completed] turns true it animates away and calls [onDismiss].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PiggyBankAmountSheet(
    piggyBank: PiggyBank,
    sheet: AmountSheetState,
    onDismiss: () -> Unit,
    onSubmit: (accountId: String, amount: BigDecimal) -> Unit,
    onInputChange: () -> Unit,
) {
    val savingState = rememberUpdatedState(sheet.saving)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // While the request runs, the sheet stays: leaving would hide whether the change was stored.
        confirmValueChange = { value -> value != SheetValue.Hidden || !savingState.value },
    )
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(sheet.completed) {
        if (sheet.completed) {
            sheetState.hide()
            currentOnDismiss()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        PiggyBankAmountForm(
            piggyBank = piggyBank,
            mode = sheet.mode,
            session = sheet.session,
            saving = sheet.saving || sheet.completed,
            error = sheet.error,
            onSubmit = onSubmit,
            onInputChange = onInputChange,
            autoFocus = true,
        )
    }
}

@Composable
private fun PiggyBankAmountForm(
    piggyBank: PiggyBank,
    mode: PiggyAmountMode,
    session: Int,
    saving: Boolean,
    error: Throwable?,
    onSubmit: (accountId: String, amount: BigDecimal) -> Unit,
    onInputChange: () -> Unit,
    autoFocus: Boolean,
    modifier: Modifier = Modifier,
) {
    val currency = piggyBank.currency
    val accounts = piggyBank.accounts
    // An amount typed for adding must not come back in the sheet for withdrawing either.
    val owner = "${piggyBank.id}:$mode"
    var selectedAccountId by rememberSaveableOf(owner, session) { defaultAccountId(piggyBank, mode) }
    var text by rememberSaveableOf(owner, session) { "" }
    var attempted by rememberSaveableOf(owner, session) { false }
    val account = accounts.firstOrNull { it.accountId == selectedAccountId } ?: accounts.firstOrNull()
    val validation = validateAmount(text, mode, piggyBank, account)
    // A calculation being typed ("100+", "100-200") is not an error until the user tries to save it.
    val showError = attempted || (text.isNotBlank() && !isAmountExpression(text))
    val errorText = if (showError) validationMessage(validation, piggyBank) else null
    val preview = amountExpressionPreview(text, evaluateAmount(text, currency.decimals), currency)
    val focusRequester = remember { FocusRequester() }

    if (autoFocus) {
        LaunchedEffect(session) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val submit = {
        attempted = true
        if (!saving && validation is AmountValidation.Valid && account != null) {
            onSubmit(account.accountId, validation.amount)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
            .animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val adding = mode == PiggyAmountMode.ADD
            CircleIcon(
                icon = if (adding) Icons.Rounded.Add else Icons.Rounded.Remove,
                contentDescription = null,
                size = 48.dp,
                containerColor = if (adding) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = if (adding) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (adding) R.string.piggy_sheet_add_title else R.string.piggy_sheet_withdraw_title,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = piggyBank.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (accounts.size > 1) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.common_account),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Column(modifier = Modifier.selectableGroup()) {
                accounts.forEach { option ->
                    AccountOption(
                        account = option,
                        piggyBank = piggyBank,
                        selected = option.accountId == account?.accountId,
                        enabled = !saving,
                        onSelect = {
                            selectedAccountId = option.accountId
                            onInputChange()
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        val setText: (String) -> Unit = { value ->
            if (value == amountInputFilter(value)) {
                text = value
                onInputChange()
            }
        }
        val fieldState = rememberAmountFieldState(text)
        var focused by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = fieldState.valueFor(text),
            onValueChange = { fieldState.onEdit(it, text, setText) },
            label = { Text(stringResource(R.string.common_amount)) },
            suffix = { Text(currencySymbol(currency)) },
            singleLine = true,
            enabled = !saving,
            isError = errorText != null,
            supportingText = {
                val hint = errorText ?: preview ?: hintText(mode, piggyBank, account)
                if (hint != null) Text(hint)
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            textStyle = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused },
        )
        AnimatedVisibility(visible = focused && !saving) {
            AmountOperatorKeys(
                state = fieldState,
                text = text,
                onValueChange = setText,
                currency = currency,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        val quickFill = quickFillAmount(mode, piggyBank, account)
        if (quickFill != null) {
            Spacer(Modifier.height(4.dp))
            val label = if (mode == PiggyAmountMode.ADD) {
                stringResource(R.string.piggy_sheet_fill_left, moneyString(quickFill, currency))
            } else {
                stringResource(R.string.piggy_sheet_fill_all, moneyString(quickFill, currency))
            }
            AssistChip(
                onClick = {
                    text = formatAmountPlain(quickFill, currency.decimals)
                    onInputChange()
                },
                enabled = !saving,
                label = { Text(label) },
                leadingIcon = {
                    Icon(
                        imageVector = if (mode == PiggyAmountMode.ADD) Icons.Rounded.Flag else Icons.Rounded.SelectAll,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }

        if (mode == PiggyAmountMode.ADD) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.piggy_sheet_add_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (error != null) {
            Spacer(Modifier.height(16.dp))
            InfoBanner(text = changeErrorText(error), tone = BannerTone.Error)
        }

        Spacer(Modifier.height(24.dp))
        Button(
            onClick = submit,
            enabled = !saving,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            if (saving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current,
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.common_saving))
            } else {
                Icon(
                    imageVector = if (mode == PiggyAmountMode.ADD) Icons.Rounded.Add else Icons.Rounded.Remove,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(
                    stringResource(if (mode == PiggyAmountMode.ADD) R.string.common_add else R.string.piggy_withdraw),
                )
            }
        }
    }
}

@Composable
private fun AccountOption(
    account: PiggyBankAccount,
    piggyBank: PiggyBank,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .clip(MaterialTheme.shapes.medium)
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = 56.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account.accountName,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.piggy_sheet_saved_on_account,
                        moneyString(account.currentAmount, piggyBank.currency),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun validationMessage(validation: AmountValidation, piggyBank: PiggyBank): String? = when (validation) {
    AmountValidation.Empty, AmountValidation.Invalid -> stringResource(R.string.piggy_error_invalid)
    AmountValidation.NotPositive -> stringResource(R.string.piggy_error_positive)
    is AmountValidation.TooManyDecimals ->
        if (validation.maxDecimals == 0) {
            stringResource(R.string.piggy_error_whole)
        } else {
            pluralStringResource(R.plurals.piggy_error_decimals, validation.maxDecimals, validation.maxDecimals)
        }
    is AmountValidation.OverTarget ->
        stringResource(R.string.piggy_error_over_target, moneyString(validation.max, piggyBank.currency))
    is AmountValidation.OverSaved ->
        stringResource(R.string.piggy_error_over_saved, moneyString(validation.max, piggyBank.currency))
    is AmountValidation.Valid -> null
}

/** Supporting text under the field when there is no error. */
@Composable
private fun hintText(mode: PiggyAmountMode, piggyBank: PiggyBank, account: PiggyBankAccount?): String? = when (mode) {
    PiggyAmountMode.ADD -> leftToSave(piggyBank)?.let {
        stringResource(R.string.piggy_left_to_save, moneyString(it, piggyBank.currency))
    }
    PiggyAmountMode.WITHDRAW -> account?.let {
        stringResource(R.string.piggy_sheet_hint_saved, moneyString(it.currentAmount, piggyBank.currency))
    }
}

/** The amount a quick-fill chip enters: the rest to the target, or everything saved on the account. */
private fun quickFillAmount(mode: PiggyAmountMode, piggyBank: PiggyBank, account: PiggyBankAccount?): BigDecimal? =
    when (mode) {
        PiggyAmountMode.ADD -> leftToSave(piggyBank)
        PiggyAmountMode.WITHDRAW -> account?.currentAmount
    }?.takeIf { it.signum() > 0 }

private fun leftToSave(piggyBank: PiggyBank): BigDecimal? {
    val target = piggyBank.targetAmount?.takeIf { it.signum() > 0 } ?: return null
    return (piggyBank.leftToSave ?: target.subtract(piggyBank.currentAmount)).max(BigDecimal.ZERO)
}

/**
 * Text for a failed change. Validation errors (from the server or the repository's own checks) carry a specific
 * message, shown as is; other failures use the shared Czech error texts.
 */
@Composable
private fun changeErrorText(error: Throwable): String {
    if (error is FireflyException.Validation) {
        val fieldMessage = error.fieldErrors.values.flatten().firstOrNull { it.isNotBlank() }?.trim()
        if (fieldMessage != null) return fieldMessage
        val message = error.message?.trim()
        if (!message.isNullOrEmpty()) return message
    }
    return errorMessage(error)
}

@Preview(name = "Přidat do pokladničky", showBackground = true)
@Composable
private fun PiggyBankAmountFormPreview() {
    LampyrisTheme(dynamicColor = false) {
        Surface {
            PiggyBankAmountForm(
                piggyBank = piggyBankPreviewData()[1].copy(
                    currentAmount = BigDecimal("12300.00"),
                    leftToSave = BigDecimal("17700.00"),
                    percentage = 41.0,
                ),
                mode = PiggyAmountMode.ADD,
                session = 1,
                saving = false,
                error = null,
                onSubmit = { _, _ -> },
                onInputChange = {},
                autoFocus = false,
                modifier = Modifier.padding(top = 24.dp),
            )
        }
    }
}

@Preview(name = "Vybrat z pokladničky", showBackground = true)
@Composable
private fun PiggyBankWithdrawFormPreview() {
    LampyrisTheme(dynamicColor = false) {
        Surface {
            PiggyBankAmountForm(
                piggyBank = piggyBankPreviewData()[0],
                mode = PiggyAmountMode.WITHDRAW,
                session = 1,
                saving = false,
                error = FireflyException.Validation(
                    "invalid",
                    mapOf("accounts.0.current_amount" to listOf("Z pokladničky nelze vybrat víc, než je na tomto účtu naspořeno.")),
                ),
                onSubmit = { _, _ -> },
                onInputChange = {},
                autoFocus = false,
                modifier = Modifier.padding(top = 24.dp),
            )
        }
    }
}

