package cz.vymak.lampyris.ui.budgets

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.components.AmountOperatorKeys
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberAmountFieldState
import cz.vymak.lampyris.ui.format.MAX_AMOUNT_EXPRESSION_LENGTH
import cz.vymak.lampyris.ui.format.amountExpressionPreview
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.formatPeriod
import cz.vymak.lampyris.ui.format.isAmountExpression
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import androidx.compose.ui.platform.LocalConfiguration
import java.util.UUID

/**
 * Bottom sheet that sets the amount of [budget] for exactly [start]..[end] (both inclusive): it creates the budget
 * limit of that period, updates it, or (after a destructive confirmation) removes it, through
 * `ManagementRepository.setBudgetLimit`. Shows the period, the current limit and the spending, offers quick amounts
 * ("Jako minulý měsíc", "Podle utraceného") and explains how an auto-budget behaves. Used by the budget screens and
 * the dashboard.
 *
 * [budget] should be loaded for the same period (its limits and spending are shown, see [budgetIn]). The sheet hides itself before
 * calling [onSaved] (after a successful write; `repository.changes` then reloads every screen) or [onDismiss]; the
 * caller removes it from composition in both.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetLimitDialog(
    budget: Budget,
    start: LocalDate,
    end: LocalDate,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: BudgetLimitViewModel = viewModel(key = "budget-limit:${budget.id}:$start:$end") {
        BudgetLimitViewModel(container.repository, container.management, budget, start, end)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    // One id per opening: the ViewModel outlives the sheet, results of an earlier opening must not close this one.
    val session = rememberSaveable { UUID.randomUUID().toString() }
    val save = state.save?.takeIf { it.session == session }
    val saving = save?.saving == true
    val busy = saving || save?.done == true

    var typed by rememberSaveable(session) { mutableStateOf<String?>(null) }
    var typedCurrency by rememberSaveable(session) { mutableStateOf<String?>(null) }
    val entry = LimitEntry(typed, typedCurrency)
    val (info, text) = remember(budget, start, end, state.primary, state.currencies, entry) {
        limitSheetContent(budget, start, end, state.primary, entry, state.currencies)
    }
    val currency = info.currency
    val decimals = currency?.decimals ?: 2
    val touch: (LimitEntry) -> Unit = {
        typed = it.text
        typedCurrency = it.currencyCode
    }
    var attempted by rememberSaveable(session) { mutableStateOf(false) }
    var confirmRemove by rememberSaveable(session) { mutableStateOf(false) }

    val savingState = rememberUpdatedState(saving)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // While the request runs, the sheet stays: leaving would hide whether the change was stored.
        confirmValueChange = { value -> value != SheetValue.Hidden || !savingState.value },
    )
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnSaved by rememberUpdatedState(onSaved)
    val close: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            if (!sheetState.isVisible) currentOnDismiss()
        }
    }
    LaunchedEffect(save?.done) {
        if (save?.done == true) {
            sheetState.hide()
            currentOnSaved()
        }
    }

    val validPeriod = start.isBefore(end)
    // Without any limit the currency is the automatic amount's or the primary one: wait for them.
    val ready = state.currenciesLoaded || info.exact != null || info.others.isNotEmpty()
    val input = parseAmountInput(text, decimals)
    val exact = info.exact
    val submit: () -> Unit = submit@{
        attempted = true
        if (busy || !validPeriod || !ready) return@submit
        when {
            input is AmountInput.Valid ->
                if (exact != null && exact.amount.compareTo(input.amount) == 0 && exact.currency.code == currency?.code) {
                    close() // nothing changed
                } else {
                    viewModel.save(session, input.amount, currency?.code)
                }
            (input is AmountInput.Blank || input is AmountInput.Zero) && exact != null -> confirmRemove = true
            else -> Unit // the field shows why
        }
    }

    val serverError = save?.error
    val serverFieldError = (serverError as? FireflyException.Validation)?.fieldErrors
        ?.filterKeys { it == "amount" || it == "currency_code" || it == "currency_id" }
        ?.values?.flatten()?.firstOrNull { it.isNotBlank() }
    // A calculation being typed ("5000+", "5000-6000") is not an error until the user tries to save it.
    val showLocal = attempted || (text.isNotBlank() && !isAmountExpression(text))
    val localError = localAmountError(input, hasLimit = exact != null, show = showLocal)
    val preview = amountExpressionPreview(text, (input as? AmountInput.Valid)?.amount, currency)
    val previous = state.previousLimits
        ?.let { limits -> limits.firstOrNull { it.currency.code == currency?.code } ?: limits.takeIf { currency == null }?.firstOrNull() }
        ?.amount
    val periodValid = remember(start, end) { if (end.isBefore(start)) null else Period(start, end) }

    ModalBottomSheet(
        onDismissRequest = currentOnDismiss,
        sheetState = sheetState,
    ) {
        BudgetLimitForm(
            budgetName = budget.name,
            periodLabel = periodValid?.label ?: formatPeriod(start, end),
            info = info,
            previousAmount = previous,
            previousIsMonth = periodValid?.isWholeMonth == true,
            text = text,
            onTextChange = { value ->
                if (value.length <= MAX_AMOUNT_EXPRESSION_LENGTH && value == amountInputFilter(value)) {
                    touch(entry.touched(currency, value))
                    viewModel.clearError(session)
                }
            },
            fieldError = serverFieldError ?: localError,
            amountPreview = preview,
            error = serverError?.takeIf { serverFieldError == null },
            saving = busy,
            canSave = validPeriod && ready,
            validPeriod = validPeriod,
            onRemove = {
                if (!busy) {
                    // The confirmation names this limit: it must not turn into the one in another currency.
                    touch(entry.touched(currency))
                    confirmRemove = true
                }
            },
            onCancel = close,
            onSave = submit,
        )
    }

    if (confirmRemove && exact != null) {
        ConfirmDialog(
            title = stringResource(R.string.budgets_limit_remove_title),
            text = stringResource(
                R.string.budgets_limit_remove_text,
                moneyString(exact.amount, exact.currency),
                budget.name,
                periodValid?.label ?: formatPeriod(start, end),
            ),
            confirmLabel = stringResource(R.string.budgets_limit_remove),
            dismissLabel = stringResource(R.string.budgets_limit_keep),
            destructive = true,
            onConfirm = {
                confirmRemove = false
                viewModel.save(session, null, exact.currency.code)
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

/** Overlapping limits named in the warning. */
private const val MAX_LISTED_OTHERS = 3

/** Czech message for a locally invalid amount; null when the amount is fine (or the message would be premature). */
@Composable
private fun localAmountError(input: AmountInput, hasLimit: Boolean, show: Boolean): String? {
    if (!show) return null
    return when (input) {
        AmountInput.Blank -> if (hasLimit) null else stringResource(R.string.budgets_limit_amount_required)
        AmountInput.Zero -> if (hasLimit) null else stringResource(R.string.budgets_error_amount_positive)
        else -> amountErrorText(input)
    }
}

/** Message for an amount that cannot be sent (blank and zero are handled by the callers). */
@Composable
internal fun amountErrorText(input: AmountInput): String? = when (input) {
    AmountInput.Blank -> stringResource(R.string.budgets_error_amount_required)
    AmountInput.Invalid -> stringResource(R.string.budgets_error_amount_invalid)
    AmountInput.Negative, AmountInput.Zero -> stringResource(R.string.budgets_error_amount_positive)
    AmountInput.TooLarge -> stringResource(R.string.budgets_error_amount_too_large)
    is AmountInput.TooManyDecimals -> if (input.maxDecimals == 0) {
        stringResource(R.string.budgets_error_amount_whole)
    } else {
        pluralStringResource(R.plurals.budgets_error_amount_decimals, input.maxDecimals, input.maxDecimals)
    }
    is AmountInput.Valid -> null
}

/** Czech label of an auto-budget period ("měsíčně"). */
@StringRes
internal fun budgetPeriodLabelRes(period: BudgetPeriod): Int = when (period) {
    BudgetPeriod.DAILY -> R.string.common_freq_daily
    BudgetPeriod.WEEKLY -> R.string.common_freq_weekly
    BudgetPeriod.MONTHLY -> R.string.common_freq_monthly
    BudgetPeriod.QUARTERLY -> R.string.common_freq_quarterly
    BudgetPeriod.HALF_YEAR -> R.string.common_freq_half_year
    BudgetPeriod.YEARLY -> R.string.common_freq_yearly
}

/** Czech name of an auto-budget type. */
@StringRes
internal fun autoBudgetTypeLabelRes(type: AutoBudgetType): Int = when (type) {
    AutoBudgetType.NONE -> R.string.budgets_auto_none
    AutoBudgetType.RESET -> R.string.budgets_auto_reset
    AutoBudgetType.ROLLOVER -> R.string.budgets_auto_rollover
    AutoBudgetType.ADJUSTED -> R.string.budgets_auto_adjusted
}

/** Stateless content of [BudgetLimitDialog] (previewable). */
@Composable
internal fun BudgetLimitForm(
    budgetName: String,
    periodLabel: String,
    info: BudgetLimitInfo,
    previousAmount: BigDecimal?,
    previousIsMonth: Boolean,
    text: String,
    onTextChange: (String) -> Unit,
    fieldError: String?,
    error: Throwable?,
    saving: Boolean,
    canSave: Boolean,
    validPeriod: Boolean,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    amountPreview: String? = null,
) {
    val currency = info.currency
    val decimals = currency?.decimals ?: 2
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
            .animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(
                icon = Icons.Rounded.Flag,
                contentDescription = null,
                size = 48.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = stringResource(R.string.budgets_limit_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = stringResource(R.string.budgets_limit_subtitle, budgetName, periodLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LimitFigure(
                label = stringResource(R.string.budgets_limit_current),
                amount = info.exact?.amount,
                currency = info.exact?.currency ?: currency,
                emptyText = stringResource(R.string.budgets_limit_none),
                modifier = Modifier.weight(1f),
            )
            LimitFigure(
                label = stringResource(R.string.common_spent),
                amount = info.spent,
                currency = currency,
                emptyText = stringResource(R.string.budgets_value_missing),
                modifier = Modifier.weight(1f),
            )
        }

        if (!validPeriod) {
            Spacer(Modifier.height(16.dp))
            InfoBanner(text = stringResource(R.string.budgets_limit_one_day), tone = BannerTone.Warning)
        }
        if (info.others.isNotEmpty() && currency != null) {
            Spacer(Modifier.height(16.dp))
            // A year can overlap twelve monthly limits: name a few, the rest is implied.
            val others = info.others
                .take(MAX_LISTED_OTHERS)
                .map { limit -> formatPeriod(limit.start, limit.end) + ": " + moneyString(limit.amount, limit.currency) }
                .joinToString("; ") + if (info.others.size > MAX_LISTED_OTHERS) "; …" else ""
            InfoBanner(
                text = stringResource(
                    if (info.exact == null) R.string.budgets_limit_overlap_new else R.string.budgets_limit_overlap,
                    others,
                ),
                icon = Icons.Rounded.Layers,
                tone = BannerTone.Warning,
            )
        }
        if (info.hasAutoBudget) {
            Spacer(Modifier.height(16.dp))
            val autoAmount = info.autoAmount
            val locale = LocalConfiguration.current.locales[0]
            val periodText = info.autoPeriod?.let { stringResource(budgetPeriodLabelRes(it)).lowercase(locale) }
            // Inside the sentence: "(pevná částka, ...)", not "(Pevná částka, ...)".
            val typeText = stringResource(autoBudgetTypeLabelRes(info.autoBudget)).replaceFirstChar { it.lowercase(locale) }
            val autoCurrency = info.autoCurrency
            val base = if (autoAmount != null && autoCurrency != null && periodText != null) {
                stringResource(R.string.budgets_limit_auto_note, typeText, moneyString(autoAmount, autoCurrency), periodText)
            } else {
                stringResource(R.string.budgets_limit_auto_note_short, typeText)
            }
            val textWithCarry = if (info.autoCarriesOver) base + " " + stringResource(R.string.budgets_limit_auto_carry) else base
            InfoBanner(text = textWithCarry, icon = Icons.Rounded.AutoMode)
        }

        Spacer(Modifier.height(20.dp))
        val fieldState = rememberAmountFieldState(text)
        var focused by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = fieldState.valueFor(text),
            onValueChange = { fieldState.onEdit(it, text, onTextChange) },
            label = { Text(stringResource(R.string.budgets_limit_amount_label)) },
            suffix = currency?.let { { Text(currencySymbol(it)) } },
            singleLine = true,
            enabled = !saving,
            isError = fieldError != null,
            supportingText = {
                val hint = fieldError ?: amountPreview
                    ?: if (info.exact != null) stringResource(R.string.budgets_limit_amount_hint_remove) else null
                if (hint != null) Text(hint)
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave() }),
            textStyle = MaterialTheme.typography.titleLarge.tabular,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
        )
        AnimatedVisibility(visible = focused && !saving) {
            AmountOperatorKeys(
                state = fieldState,
                text = text,
                onValueChange = onTextChange,
                currency = currency,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        val spentCurrency = currency?.takeIf { info.spent.signum() > 0 }
        if (previousAmount != null || spentCurrency != null || info.exact != null) {
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (previousAmount != null && currency != null) {
                    val label = stringResource(
                        if (previousIsMonth) R.string.budgets_limit_like_last_month else R.string.budgets_limit_like_last_period,
                        moneyString(previousAmount, currency),
                    )
                    AssistChip(
                        onClick = { onTextChange(formatAmountPlain(previousAmount, decimals)) },
                        enabled = !saving,
                        label = { Text(label) },
                        leadingIcon = { ChipIcon(Icons.Rounded.History) },
                    )
                }
                if (spentCurrency != null) {
                    AssistChip(
                        onClick = { onTextChange(formatAmountPlain(info.spent, decimals)) },
                        enabled = !saving,
                        label = { Text(stringResource(R.string.budgets_limit_by_spent, moneyString(info.spent, spentCurrency))) },
                        leadingIcon = { ChipIcon(Icons.AutoMirrored.Rounded.ReceiptLong) },
                    )
                }
                if (info.exact != null) {
                    val errorColor = MaterialTheme.colorScheme.error
                    AssistChip(
                        onClick = onRemove,
                        enabled = !saving,
                        label = { Text(stringResource(R.string.budgets_limit_remove)) },
                        leadingIcon = { ChipIcon(Icons.Rounded.Close) },
                        colors = AssistChipDefaults.assistChipColors(
                            labelColor = errorColor,
                            leadingIconContentColor = errorColor,
                        ),
                    )
                }
            }
        }

        if (error != null) {
            Spacer(Modifier.height(16.dp))
            InfoBanner(text = limitErrorText(error), tone = BannerTone.Error)
        }

        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onCancel,
                enabled = !saving,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp),
            ) {
                Text(stringResource(R.string.common_cancel))
            }
            Button(
                onClick = onSave,
                enabled = !saving && canSave,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp),
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.common_saving), maxLines = 1)
                } else {
                    Text(stringResource(R.string.common_save))
                }
            }
        }
    }
}

@Composable
private fun ChipIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
}

/** Current limit or spending as a small labelled figure on a tonal tile. */
@Composable
private fun LimitFigure(
    label: String,
    amount: BigDecimal?,
    currency: Currency?,
    emptyText: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            if (amount != null && currency != null) {
                MoneyText(amount = amount, currency = currency, style = MaterialTheme.typography.titleMedium)
            } else {
                Text(text = emptyText, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/**
 * Text of a failed save. The server's validation message (e.g. "There is already a budget limit ...") is shown as
 * is; other failures use the shared Czech error texts.
 */
@Composable
internal fun limitErrorText(error: Throwable): String {
    if (error is FireflyException.Validation) {
        val fieldMessage = error.fieldErrors.values.flatten().firstOrNull { it.isNotBlank() }?.trim()
        if (fieldMessage != null) return stringResource(R.string.common_error_validation_with_message, fieldMessage)
    }
    return errorMessage(error)
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

@Preview(name = "Limit rozpočtu", showBackground = true)
@Composable
private fun BudgetLimitFormPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            val budget = BudgetPreviewData.autoBudget
            BudgetLimitForm(
                budgetName = budget.name,
                periodLabel = BudgetPreviewData.period.label,
                info = budgetLimitInfo(budget, BudgetPreviewData.period.start, BudgetPreviewData.period.end, BudgetPreviewData.czk),
                previousAmount = BigDecimal("8500"),
                previousIsMonth = true,
                text = "9000",
                onTextChange = {},
                fieldError = null,
                error = null,
                saving = false,
                canSave = true,
                validPeriod = true,
                onRemove = {},
                onCancel = {},
                onSave = {},
                modifier = Modifier.padding(top = 24.dp),
            )
        }
    }
}

@Preview(name = "Limit rozpočtu – nový, tmavé", showBackground = true)
@Composable
private fun BudgetLimitFormNewPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            val budget = BudgetPreviewData.budgets.first { it.limits.isEmpty() }
            BudgetLimitForm(
                budgetName = budget.name,
                periodLabel = BudgetPreviewData.period.label,
                info = budgetLimitInfo(budget, BudgetPreviewData.period.start, BudgetPreviewData.period.end, BudgetPreviewData.czk),
                previousAmount = null,
                previousIsMonth = true,
                text = "0",
                onTextChange = {},
                fieldError = "Částka musí být větší než nula.",
                error = null,
                saving = false,
                canSave = true,
                validPeriod = true,
                onRemove = {},
                onCancel = {},
                onSave = {},
                modifier = Modifier.padding(top = 24.dp),
            )
        }
    }
}
