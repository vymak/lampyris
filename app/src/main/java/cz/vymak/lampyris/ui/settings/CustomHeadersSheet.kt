package cz.vymak.lampyris.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.settings.CustomHeaders
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionTester
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.ui.components.CustomHeadersEditor
import cz.vymak.lampyris.ui.components.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The header rows being edited in Settings; values live only in memory. [toString] hides them. */
data class CustomHeadersUiState(
    val loaded: Boolean = false,
    val headers: List<HttpHeader> = emptyList(),
    val submitted: Boolean = false,
    val saving: Boolean = false,
    val error: Throwable? = null,
    /** One-shot: saved; the sheet closes. */
    val saved: Boolean = false,
) {
    override fun toString(): String = "CustomHeadersUiState(headers=${headers.size}, saving=$saving, saved=$saved)"
}

/**
 * Settings → Vlastní hlavičky: loads the stored headers, and on "Otestovat a uložit" tests the connection with the
 * stored server and token and the new headers before it stores them (a wrong header would lock the app out).
 */
class CustomHeadersViewModel(
    private val settings: SettingsRepository,
    private val tester: ConnectionTester,
) : ViewModel() {

    private val _state = MutableStateFlow(CustomHeadersUiState())
    val state: StateFlow<CustomHeadersUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** The sheet opened: start from what is stored (not from an earlier, cancelled edit). */
    fun open() {
        loadJob?.cancel()
        _state.value = CustomHeadersUiState()
        loadJob = viewModelScope.launch {
            val stored = try {
                settings.credentials()?.headers.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            _state.update { it.copy(loaded = true, headers = stored.ifEmpty { listOf(HttpHeader("", "")) }) }
        }
    }

    /** The sheet closed: the typed values do not stay in memory while Settings is on the back stack. */
    fun close() {
        if (_state.value.saving) return // the save finishes and its result is dropped with the next open()
        loadJob?.cancel()
        _state.value = CustomHeadersUiState()
    }

    fun onAdd() = _state.update {
        if (it.headers.size >= CustomHeaders.MAX_HEADERS) it else it.copy(headers = it.headers + HttpHeader("", ""))
    }

    fun onChange(index: Int, header: HttpHeader) = _state.update { state ->
        if (index !in state.headers.indices) state else state.copy(headers = state.headers.toMutableList().also { it[index] = header }, error = null)
    }

    fun onRemove(index: Int) = _state.update { state ->
        if (index !in state.headers.indices) state else state.copy(headers = state.headers.filterIndexed { i, _ -> i != index }, error = null)
    }

    fun save() {
        val current = _state.value
        if (current.saving || !current.loaded) return
        if (CustomHeaders.problems(current.headers).isNotEmpty()) {
            _state.update { it.copy(submitted = true) }
            return
        }
        val headers = CustomHeaders.clean(current.headers)
        _state.update { it.copy(submitted = true, saving = true, error = null) }
        viewModelScope.launch {
            try {
                val credentials = settings.credentials() ?: error("Not connected to a server")
                tester.test(credentials.baseUrl, credentials.token, headers)
                settings.saveHeaders(headers)
                _state.update { it.copy(saving = false, saved = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(saving = false, error = e) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomHeadersSheet(onDismiss: () -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: CustomHeadersViewModel = viewModel(key = "custom-headers") {
        CustomHeadersViewModel(container.settingsRepository, container.connectionTester)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    DisposableEffect(viewModel) {
        viewModel.open()
        onDispose { viewModel.close() }
    }
    LaunchedEffect(state.saved) {
        if (state.saved) onDismiss()
    }
    val saving by rememberUpdatedState(state.saving)
    ModalBottomSheet(
        onDismissRequest = { if (!state.saving) onDismiss() },
        // A swipe must not hide the sheet while the connection test runs either.
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { value -> value != SheetValue.Hidden || !saving },
        ),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_headers_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            if (state.loaded) {
                CustomHeadersEditor(
                    headers = state.headers,
                    showErrors = state.submitted,
                    enabled = !state.saving,
                    onAdd = viewModel::onAdd,
                    onChange = viewModel::onChange,
                    onRemove = viewModel::onRemove,
                )
            }
            state.error?.let { error ->
                Text(
                    text = errorMessage(resources, error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, enabled = !state.saving) {
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = viewModel::save, enabled = state.loaded && !state.saving) {
                    if (state.saving) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_headers_save))
                }
            }
        }
    }
}
