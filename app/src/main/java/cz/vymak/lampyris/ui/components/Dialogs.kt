package cz.vymak.lampyris.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.common.Period
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * A confirmation dialog. [onConfirm] is called when the confirm button is pressed and [onDismiss] on cancel, back or
 * outside tap; the dialog does not hide itself, so set your `show` flag to false in both. With [destructive] the
 * confirm button is in the error colour (e.g. "Smazat").
 */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    dismissLabel: String? = null,
    icon: ImageVector? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = if (icon != null) {
            { Icon(imageVector = icon, contentDescription = null) }
        } else {
            null
        },
        title = { Text(text = title) },
        text = { Text(text = text) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = if (destructive) {
                    ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.textButtonColors()
                },
            ) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = dismissLabel ?: stringResource(R.string.common_cancel))
            }
        },
    )
}

/**
 * Material 3 date range picker in a dialog, preselecting [initial]. [onConfirm] gets the chosen inclusive range (a
 * single tapped day gives a one-day period); the dialog does not hide itself, hide it in [onConfirm] and [onDismiss].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRangePickerDialog(
    initial: Period?,
    onDismiss: () -> Unit,
    onConfirm: (Period) -> Unit,
) {
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initial?.start?.toUtcMillis(),
        initialSelectedEndDateMillis = initial?.end?.toUtcMillis(),
    )
    val startMillis = state.selectedStartDateMillis
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = startMillis != null,
                onClick = {
                    val start = state.selectedStartDateMillis?.utcMillisToLocalDate()
                    if (start != null) {
                        val end = state.selectedEndDateMillis?.utcMillisToLocalDate() ?: start
                        onConfirm(if (end.isBefore(start)) Period(end, start) else Period(start, end))
                    }
                },
            ) {
                Text(stringResource(R.string.common_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
        DateRangePicker(
            state = state,
            modifier = Modifier.weight(1f),
            showModeToggle = true,
        )
    }
}

/**
 * Material 3 single date picker in a dialog, preselecting [initial]. Like [DateRangePickerDialog] it does not hide
 * itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SingleDatePickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.toUtcMillis())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    val date = state.selectedDateMillis?.utcMillisToLocalDate()
                    if (date != null) onConfirm(date)
                },
            ) {
                Text(stringResource(R.string.common_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
        DatePicker(state = state, showModeToggle = true)
    }
}

/** Midnight UTC of this date in epoch millis, the format of Material 3 date pickers. */
fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

/** Date of UTC epoch millis as returned by Material 3 date pickers. */
fun Long.utcMillisToLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
