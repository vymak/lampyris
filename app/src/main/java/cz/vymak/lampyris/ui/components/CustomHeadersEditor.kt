package cz.vymak.lampyris.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.settings.CustomHeaders
import cz.vymak.lampyris.domain.HttpHeader

/**
 * Rows of extra HTTP headers (name and a hidden value) with "Přidat hlavičku"; onboarding and Settings use it.
 * [showErrors]: show the [CustomHeaders.problems] of the rows (after a connection attempt).
 */
@Composable
internal fun CustomHeadersEditor(
    headers: List<HttpHeader>,
    showErrors: Boolean,
    enabled: Boolean,
    onAdd: () -> Unit,
    onChange: (Int, HttpHeader) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val problems = CustomHeaders.problems(headers)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.onboarding_headers_text),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        headers.forEachIndexed { index, header ->
            // Rows have no ids: keyed by the count too, so removing a row hides every revealed value again instead of
            // revealing the secret that moved into a revealed row's place.
            key(headers.size, index) {
                HeaderRow(
                    header = header,
                    error = problems[index]?.takeIf { showErrors }?.let { problemText(it) },
                    enabled = enabled,
                    onChange = { onChange(index, it) },
                    onRemove = { onRemove(index) },
                )
            }
        }
        if (headers.size < CustomHeaders.MAX_HEADERS) {
            TextButton(onClick = onAdd, enabled = enabled) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.onboarding_headers_add))
            }
        }
    }
}

@Composable
private fun HeaderRow(
    header: HttpHeader,
    error: String?,
    enabled: Boolean,
    onChange: (HttpHeader) -> Unit,
    onRemove: () -> Unit,
) {
    var valueVisible by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = header.name,
                onValueChange = { onChange(header.copy(name = it.take(CustomHeaders.MAX_NAME_LENGTH))) },
                label = { Text(stringResource(R.string.onboarding_headers_name)) },
                placeholder = { Text("CF-Access-Client-Id", maxLines = 1) },
                singleLine = true,
                enabled = enabled,
                isError = error != null,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                ),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRemove, enabled = enabled) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.onboarding_headers_remove))
            }
        }
        OutlinedTextField(
            value = header.value,
            onValueChange = { onChange(header.copy(value = it.take(CustomHeaders.MAX_VALUE_LENGTH))) },
            label = { Text(stringResource(R.string.onboarding_headers_value)) },
            singleLine = true,
            enabled = enabled,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            visualTransformation = if (valueVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
            ),
            trailingIcon = {
                IconButton(onClick = { valueVisible = !valueVisible }) {
                    Icon(
                        imageVector = if (valueVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = stringResource(
                            if (valueVisible) R.string.onboarding_headers_value_hide else R.string.onboarding_headers_value_show,
                        ),
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 48.dp),
        )
    }
}

@Composable
private fun problemText(problem: CustomHeaders.Problem): String = when (problem) {
    CustomHeaders.Problem.NAME_MISSING -> stringResource(R.string.onboarding_headers_error_name_missing)
    CustomHeaders.Problem.NAME_INVALID -> stringResource(R.string.onboarding_headers_error_name_invalid)
    CustomHeaders.Problem.NAME_RESERVED -> stringResource(R.string.onboarding_headers_error_name_reserved)
    CustomHeaders.Problem.NAME_DUPLICATE -> stringResource(R.string.onboarding_headers_error_name_duplicate)
    CustomHeaders.Problem.VALUE_MISSING -> stringResource(R.string.onboarding_headers_error_value_missing)
    CustomHeaders.Problem.VALUE_INVALID -> stringResource(R.string.onboarding_headers_error_value_invalid)
    CustomHeaders.Problem.TOO_MANY -> stringResource(R.string.onboarding_headers_error_too_many, CustomHeaders.MAX_HEADERS)
}
